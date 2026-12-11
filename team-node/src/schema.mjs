// InnoDB only: metadata and original images commit/restore as one database.
export const SCHEMA_VERSION = 33;
export const INVOICE_READY_NOTIFICATION = 'invoice_ready';
export const WORK_NOTIFICATION_EVENTS = Object.freeze(['returned','approved','cancelled']);
export const WORK_RECEIVED_NOTIFICATION = 'received';
export const WEEKLY_MISSING_NOTIFICATION = 'weekly_missing';
export const CORRECTION_REQUEST_NOTIFICATION = 'correction_req';
export const SIGNATURE_RECEIVED_NOTIFICATION = 'signature_added';
export const MANAGER_WORK_NOTIFICATION = 'work_submitted';
export const MANAGER_MISSING_NOTIFICATION = 'missing_work';
export const MANAGER_SUMMARY_EVENTS = Object.freeze({daily:'manager_daily',weekly:'manager_weekly'});
export const LEAVE_NOTIFICATION_EVENTS = Object.freeze(['leave_approved','leave_rejected']);
export const LEAVE_REQUEST_NOTIFICATION = 'leave_requested';
export const WORKFLOW_EVENT_CHECK = "CHECK(event IN ('" +
  [...WORK_NOTIFICATION_EVENTS, ...LEAVE_NOTIFICATION_EVENTS, LEAVE_REQUEST_NOTIFICATION, WORK_RECEIVED_NOTIFICATION,
    WEEKLY_MISSING_NOTIFICATION, CORRECTION_REQUEST_NOTIFICATION, SIGNATURE_RECEIVED_NOTIFICATION, MANAGER_WORK_NOTIFICATION,
    MANAGER_MISSING_NOTIFICATION, INVOICE_READY_NOTIFICATION, ...Object.values(MANAGER_SUMMARY_EVENTS)].join("','") + "'))";
export const TABLES = ['users', 'projects', 'assignments', 'entries', 'receipts', 'receipt_files',
  'entry_receipts', 'absences', 'snoozes', 'reminders', 'audit', 'apk_worker_links', 'apk_project_links', 'apk_work', 'leave_requests', 'week_signatures', 'whatsapp_incoming', 'whatsapp_sessions', 'reminder_schedules', 'whatsapp_work_requests', 'customer_workflows', 'workflow_notifications', 'period_signatures', 'work_corrections', 'signature_reminders', 'bestelling_mail_policies', 'bestelling_mail_alerts', 'timewax_access', 'apk_worker_defaults', 'staff_correction_requests', 'whatsapp_template_drafts', 'whatsapp_delivery_window', 'whatsapp_event_settings', 'whatsapp_weekly_missing', 'whatsapp_manager_summaries', 'receipt_corrections', 'timewax_pilot_snapshots', 'timewax_observations'];
const engine = ' ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci';
export const SCHEMA = [
  `CREATE TABLE IF NOT EXISTS application_locks (id VARCHAR(32) PRIMARY KEY)`,
  `CREATE TABLE IF NOT EXISTS schema_versions (version INT PRIMARY KEY, applied_at VARCHAR(32) NOT NULL)`,
  `CREATE TABLE IF NOT EXISTS users (
    id VARCHAR(32) PRIMARY KEY, username VARCHAR(64) COLLATE utf8mb4_bin NOT NULL UNIQUE, name VARCHAR(100) NOT NULL,
    password_hash VARCHAR(150) NOT NULL, role VARCHAR(16) NOT NULL, active TINYINT NOT NULL DEFAULT 1,
    phone VARCHAR(30) NOT NULL DEFAULT '', whatsapp_opt_in TINYINT NOT NULL DEFAULT 0,
    preferred_language VARCHAR(8) NOT NULL DEFAULT 'tr',
    work_days VARCHAR(32) NOT NULL DEFAULT '[0,1,2,3,4]', created_at VARCHAR(32) NOT NULL,
    CHECK(role IN ('admin','employee')), CHECK(active IN (0,1)), CHECK(whatsapp_opt_in IN (0,1)))`,
  `CREATE TABLE IF NOT EXISTS sessions (
    hash CHAR(64) PRIMARY KEY, user_id VARCHAR(32) NOT NULL, expires_at VARCHAR(32) NOT NULL,
    FOREIGN KEY(user_id) REFERENCES users(id), INDEX(expires_at))`,
  `CREATE TABLE IF NOT EXISTS login_attempts (
    id BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY, ip VARCHAR(128) NOT NULL, created_at VARCHAR(32) NOT NULL,
    INDEX login_attempts_ip_time(ip,created_at))`,
  `CREATE TABLE IF NOT EXISTS projects (
    id VARCHAR(32) PRIMARY KEY, code VARCHAR(80) NOT NULL, name VARCHAR(200) NOT NULL,
    city VARCHAR(100) NOT NULL DEFAULT '', active TINYINT NOT NULL DEFAULT 1)`,
  `CREATE TABLE IF NOT EXISTS assignments (
    user_id VARCHAR(32) NOT NULL, project_id VARCHAR(32) NOT NULL, PRIMARY KEY(user_id,project_id),
    FOREIGN KEY(user_id) REFERENCES users(id), FOREIGN KEY(project_id) REFERENCES projects(id))`,
  `CREATE TABLE IF NOT EXISTS entries (
    id VARCHAR(32) PRIMARY KEY, client_id VARCHAR(100) NOT NULL, user_id VARCHAR(32) NOT NULL,
    work_date CHAR(10) NOT NULL, project_id VARCHAR(32) NOT NULL, \`start\` CHAR(5) NOT NULL, \`end\` CHAR(5),
    break_minutes INT NOT NULL DEFAULT 0, note TEXT NOT NULL, status VARCHAR(16) NOT NULL,
    revision INT NOT NULL DEFAULT 1, rejection_reason VARCHAR(500) NOT NULL DEFAULT '',
    created_at VARCHAR(32) NOT NULL, updated_at VARCHAR(32) NOT NULL, approved_by VARCHAR(32),
    approved_at VARCHAR(32), imported_at VARCHAR(32), UNIQUE(user_id,client_id), INDEX entries_user_day(user_id,work_date),
    FOREIGN KEY(user_id) REFERENCES users(id), FOREIGN KEY(project_id) REFERENCES projects(id),
    CONSTRAINT entries_status_allowed CHECK(status IN ('draft','submitted','rejected','approved','imported','cancelled')),
    CHECK(break_minutes BETWEEN 0 AND 720), CHECK(revision>=1))`,
  `CREATE TABLE IF NOT EXISTS receipts (
    id VARCHAR(32) PRIMARY KEY, user_id VARCHAR(32) NOT NULL, project_id VARCHAR(32), amount_cents BIGINT,
    receipt_date CHAR(10), category VARCHAR(100) NOT NULL DEFAULT '', ocr_text MEDIUMTEXT NOT NULL,
    needs_review TINYINT NOT NULL DEFAULT 1, confirmed TINYINT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'draft', revision INT NOT NULL DEFAULT 1,
    filename VARCHAR(80) NOT NULL, mime_type VARCHAR(100) NOT NULL,
    created_at VARCHAR(32) NOT NULL, updated_at VARCHAR(32) NOT NULL, approved_by VARCHAR(32), imported_at VARCHAR(32),
    FOREIGN KEY(user_id) REFERENCES users(id), FOREIGN KEY(project_id) REFERENCES projects(id),
    CONSTRAINT receipts_status_allowed CHECK(status IN ('draft','submitted','approved','imported','cancelled')), CHECK(revision>=1))`,
  `CREATE TABLE IF NOT EXISTS receipt_files (
    receipt_id VARCHAR(32) NOT NULL, kind VARCHAR(16) NOT NULL, mime_type VARCHAR(100) NOT NULL,
    data LONGBLOB NOT NULL, sha256 CHAR(64) NOT NULL, PRIMARY KEY(receipt_id,kind),
    FOREIGN KEY(receipt_id) REFERENCES receipts(id), CHECK(kind IN ('original','normalized')))`,
  `CREATE TABLE IF NOT EXISTS entry_receipts (
    entry_id VARCHAR(32) NOT NULL, receipt_id VARCHAR(32) NOT NULL UNIQUE, PRIMARY KEY(entry_id,receipt_id),
    FOREIGN KEY(entry_id) REFERENCES entries(id), FOREIGN KEY(receipt_id) REFERENCES receipts(id))`,
  `CREATE TABLE IF NOT EXISTS absences (
    user_id VARCHAR(32) NOT NULL, work_date CHAR(10) NOT NULL, created_at VARCHAR(32) NOT NULL,
    PRIMARY KEY(user_id,work_date), FOREIGN KEY(user_id) REFERENCES users(id))`,
  `CREATE TABLE IF NOT EXISTS snoozes (
    user_id VARCHAR(32) NOT NULL, work_date CHAR(10) NOT NULL, phase VARCHAR(8) NOT NULL, until_at VARCHAR(32) NOT NULL,
    PRIMARY KEY(user_id,work_date,phase), FOREIGN KEY(user_id) REFERENCES users(id), CHECK(phase IN ('start','end')))`,
  `CREATE TABLE IF NOT EXISTS reminders (
    id VARCHAR(32) PRIMARY KEY, user_id VARCHAR(32) NOT NULL, work_date CHAR(10) NOT NULL,
    phase VARCHAR(8) NOT NULL, stage INT NOT NULL, due_at VARCHAR(32) NOT NULL, cycle VARCHAR(40) NOT NULL DEFAULT 'initial',
    status VARCHAR(32) NOT NULL, message_id VARCHAR(255), detail TEXT NOT NULL,
    resolved TINYINT NOT NULL DEFAULT 0, created_at VARCHAR(32) NOT NULL, updated_at VARCHAR(32) NOT NULL,
    UNIQUE(user_id,work_date,phase,stage,cycle), INDEX(message_id),
    FOREIGN KEY(user_id) REFERENCES users(id), CHECK(phase IN ('start','end')), CHECK(stage BETWEEN 1 AND 3))`,
  `CREATE TABLE IF NOT EXISTS audit (
    id BIGINT UNSIGNED AUTO_INCREMENT PRIMARY KEY, actor_id VARCHAR(32), action VARCHAR(80) NOT NULL,
    entity_id VARCHAR(128), created_at VARCHAR(32) NOT NULL, details MEDIUMTEXT NOT NULL)`,
  `CREATE TABLE IF NOT EXISTS apk_worker_links (
    user_id VARCHAR(32) PRIMARY KEY, source_worker VARCHAR(100) NOT NULL UNIQUE,
    rate_cents INT NOT NULL, updated_at VARCHAR(32) NOT NULL,
    FOREIGN KEY(user_id) REFERENCES users(id), CHECK(rate_cents BETWEEN 0 AND 10000000))`,
  `CREATE TABLE IF NOT EXISTS apk_project_links (
    source_key VARCHAR(128) PRIMARY KEY, project_id VARCHAR(32) NOT NULL UNIQUE,
    customer_name VARCHAR(200) NOT NULL DEFAULT '', updated_at VARCHAR(32) NOT NULL,
    FOREIGN KEY(project_id) REFERENCES projects(id))`,
  `CREATE TABLE IF NOT EXISTS apk_work (
    source_id VARCHAR(128) PRIMARY KEY, user_id VARCHAR(32) NOT NULL, project_id VARCHAR(32) NOT NULL,
    work_date CHAR(10) NOT NULL, \`start\` CHAR(5) NOT NULL, \`end\` CHAR(5) NOT NULL,
    break_minutes INT NOT NULL, rate_cents INT NOT NULL, updated_at VARCHAR(32) NOT NULL, earned_cents INT DEFAULT NULL,
    FOREIGN KEY(user_id) REFERENCES users(id), FOREIGN KEY(project_id) REFERENCES projects(id),
    INDEX apk_work_worker_date(user_id,work_date))`,
  `CREATE TABLE IF NOT EXISTS leave_requests (
    id VARCHAR(32) PRIMARY KEY, client_id VARCHAR(100) NOT NULL, user_id VARCHAR(32) NOT NULL,
    start_date CHAR(10) NOT NULL, end_date CHAR(10) NOT NULL, kind VARCHAR(16) NOT NULL,
    note VARCHAR(500) NOT NULL DEFAULT '', status VARCHAR(16) NOT NULL DEFAULT 'submitted',
    revision INT NOT NULL DEFAULT 1, source VARCHAR(16) NOT NULL DEFAULT 'site',
    decision_note VARCHAR(500) NOT NULL DEFAULT '', decided_by VARCHAR(32), decided_at VARCHAR(32),
    created_at VARCHAR(32) NOT NULL, updated_at VARCHAR(32) NOT NULL,
    UNIQUE(user_id, client_id), INDEX leave_by_user(user_id, start_date, end_date),
    FOREIGN KEY(user_id) REFERENCES users(id),
    CHECK(status IN ('submitted','approved','rejected','cancelled')),
    CHECK(kind IN ('leave','sick','off','other')), CHECK(revision>=1))`,
  `CREATE TABLE IF NOT EXISTS week_signatures (
    id VARCHAR(32) PRIMARY KEY, user_id VARCHAR(32) NOT NULL,
    project_id VARCHAR(32) NOT NULL, week_start CHAR(10) NOT NULL,
    signer_name VARCHAR(100) NOT NULL, signature_png MEDIUMBLOB NOT NULL,
    image_sha256 CHAR(64) NOT NULL, work_hash CHAR(64) NOT NULL,
    revision INT NOT NULL DEFAULT 1, signed_at VARCHAR(32) NOT NULL,
    UNIQUE(user_id, project_id, week_start), INDEX week_signatures_period(week_start, project_id),
    FOREIGN KEY(user_id) REFERENCES users(id), FOREIGN KEY(project_id) REFERENCES projects(id),
    CHECK(revision>=1))`,
  `CREATE TABLE IF NOT EXISTS whatsapp_incoming (
    message_id VARCHAR(128) PRIMARY KEY, user_id VARCHAR(32), state VARCHAR(20) NOT NULL,
    reply_text VARCHAR(2000) NOT NULL DEFAULT '', created_at VARCHAR(32) NOT NULL,
    FOREIGN KEY(user_id) REFERENCES users(id))`,
  `CREATE TABLE IF NOT EXISTS whatsapp_sessions (
    user_id VARCHAR(32) PRIMARY KEY, pending_kind VARCHAR(20) NOT NULL,
    pending_json TEXT NOT NULL, expires_at VARCHAR(32) NOT NULL,
    FOREIGN KEY(user_id) REFERENCES users(id))`,
  `CREATE TABLE IF NOT EXISTS reminder_schedules (
    scope_id VARCHAR(32) PRIMARY KEY, previous_json TEXT, schedule_json TEXT,
    effective_from CHAR(10) NOT NULL, revision INT NOT NULL, updated_at VARCHAR(32) NOT NULL,
    CHECK(revision>=1))`,
  `CREATE TABLE IF NOT EXISTS whatsapp_work_requests (
    id VARCHAR(32) PRIMARY KEY, user_id VARCHAR(32) NOT NULL, work_date CHAR(10) NOT NULL,
    city VARCHAR(100) NOT NULL, company VARCHAR(200) NOT NULL, project_hint VARCHAR(200) NOT NULL DEFAULT '',
    \`start\` CHAR(5) NOT NULL, \`end\` CHAR(5), break_minutes INT NOT NULL,
    status VARCHAR(16) NOT NULL, revision INT NOT NULL DEFAULT 1, entry_id VARCHAR(32) UNIQUE,
    decision_note VARCHAR(500) NOT NULL DEFAULT '', created_at VARCHAR(32) NOT NULL, updated_at VARCHAR(32) NOT NULL,
    FOREIGN KEY(user_id) REFERENCES users(id), INDEX whatsapp_work_day(user_id,work_date,status),
    CHECK(status IN ('open','submitted','mapped','cancelled')), CHECK(revision>=1), CHECK(break_minutes BETWEEN 0 AND 720),
    CHECK((status='mapped' AND entry_id IS NOT NULL) OR (status<>'mapped' AND entry_id IS NULL)),
    CHECK((status='open' AND \`end\` IS NULL) OR (status IN ('submitted','mapped') AND \`end\` IS NOT NULL) OR status='cancelled'))`,
  `CREATE TABLE IF NOT EXISTS customer_workflows (
    customer_key CHAR(64) PRIMARY KEY, customer_name VARCHAR(200) NOT NULL,
    signature_required TINYINT NOT NULL, signature_reminder TINYINT NOT NULL, whatsapp_updates TINYINT NOT NULL,
    updated_at VARCHAR(32) NOT NULL,
    CHECK(signature_required IN (0,1)), CHECK(signature_reminder IN (0,1)), CHECK(whatsapp_updates IN (0,1)))`,
  `CREATE TABLE IF NOT EXISTS workflow_notifications (
    id CHAR(64) PRIMARY KEY, user_id VARCHAR(32) NOT NULL, entry_id VARCHAR(32) NOT NULL,
    entry_revision INT NOT NULL, event VARCHAR(16) NOT NULL, recipient_hash CHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL, message_id VARCHAR(255) UNIQUE,
    created_at VARCHAR(32) NOT NULL, updated_at VARCHAR(32) NOT NULL,
    FOREIGN KEY(user_id) REFERENCES users(id), INDEX workflow_notification_queue(status,created_at),
    CHECK(entry_revision>=1), CONSTRAINT workflow_event_allowed ${WORKFLOW_EVENT_CHECK},
    CHECK(status IN ('pending','waiting_setup','dispatching','accepted','sent','delivered','read','failed','uncertain','cancelled','expired')))`,
  `CREATE TABLE IF NOT EXISTS period_signatures (
    id VARCHAR(32) PRIMARY KEY, user_id VARCHAR(32) NOT NULL, project_id VARCHAR(32) NOT NULL,
    start_date CHAR(10) NOT NULL, end_date CHAR(10) NOT NULL, signer_name VARCHAR(100) NOT NULL,
    signature_png MEDIUMBLOB NOT NULL, image_sha256 CHAR(64) NOT NULL,
    snapshot_json MEDIUMTEXT NOT NULL, snapshot_sha256 CHAR(64) NOT NULL,
    revision INT NOT NULL, signed_at VARCHAR(32) NOT NULL,
    UNIQUE(user_id,project_id,start_date,end_date,revision),
    INDEX period_signatures_dates(start_date,end_date),
    FOREIGN KEY(user_id) REFERENCES users(id), FOREIGN KEY(project_id) REFERENCES projects(id),
    CHECK(revision>=1), CHECK(start_date<=end_date))`,
  `CREATE TABLE IF NOT EXISTS work_corrections (
    id VARCHAR(32) PRIMARY KEY, entry_id VARCHAR(32) NOT NULL, entry_revision INT NOT NULL,
    action VARCHAR(16) NOT NULL, original_json TEXT NOT NULL, change_json TEXT NOT NULL,
    state VARCHAR(16) NOT NULL, actor_id VARCHAR(32) NOT NULL,
    created_at VARCHAR(32) NOT NULL, updated_at VARCHAR(32) NOT NULL,
    UNIQUE(entry_id,entry_revision), INDEX correction_state(state,created_at),
    CHECK(entry_revision>=1), CHECK(action IN ('edit','reject','cancel')), CHECK(state IN ('prepared','completed')))`,
  `CREATE TABLE IF NOT EXISTS signature_reminders (
    id CHAR(64) PRIMARY KEY, user_id VARCHAR(32) NOT NULL, project_id VARCHAR(32) NOT NULL,
    work_date CHAR(10) NOT NULL, week_start CHAR(10) NOT NULL, recipient_hash CHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL, message_id VARCHAR(255) UNIQUE,
    created_at VARCHAR(32) NOT NULL, updated_at VARCHAR(32) NOT NULL,
    UNIQUE(user_id,project_id,work_date), INDEX signature_reminder_queue(status,work_date),
    FOREIGN KEY(user_id) REFERENCES users(id), FOREIGN KEY(project_id) REFERENCES projects(id),
    CHECK(status IN ('pending','waiting_setup','dispatching','accepted','sent','delivered','read','failed','uncertain','cancelled','expired')))`,
  `CREATE TABLE IF NOT EXISTS bestelling_mail_policies (
    user_id VARCHAR(32) NOT NULL, customer_key CHAR(64) NOT NULL, customer_name VARCHAR(200) NOT NULL,
    updated_at VARCHAR(32) NOT NULL, PRIMARY KEY(user_id,customer_key),
    FOREIGN KEY(user_id) REFERENCES users(id))`,
  `CREATE TABLE IF NOT EXISTS bestelling_mail_alerts (
    id CHAR(64) PRIMARY KEY, user_id VARCHAR(32) NOT NULL, customer_key CHAR(64) NOT NULL,
    content_sha256 CHAR(64) NOT NULL, sender_hash CHAR(64) NOT NULL, recipient_hash CHAR(64) NOT NULL,
    received_at VARCHAR(32) NOT NULL, status VARCHAR(32) NOT NULL, message_id VARCHAR(255) UNIQUE,
    created_at VARCHAR(32) NOT NULL, updated_at VARCHAR(32) NOT NULL,
    INDEX bestelling_alert_queue(status,received_at), INDEX bestelling_alert_content(customer_key,content_sha256),
    FOREIGN KEY(user_id) REFERENCES users(id),
    CHECK(status IN ('pending','dispatching','accepted','sent','delivered','read','failed','uncertain','cancelled','expired','duplicate')))`,
  `CREATE TABLE IF NOT EXISTS timewax_access (user_id VARCHAR(32) PRIMARY KEY, source_hash CHAR(64) NOT NULL, updated_at VARCHAR(32) NOT NULL, FOREIGN KEY(user_id) REFERENCES users(id))`,
  `CREATE TABLE IF NOT EXISTS apk_worker_defaults (user_id VARCHAR(32) PRIMARY KEY,
    start_min INT NOT NULL, pause_min INT NOT NULL, end_min INT NOT NULL, updated_at VARCHAR(32) NOT NULL,
    FOREIGN KEY(user_id) REFERENCES apk_worker_links(user_id),
    CHECK(start_min BETWEEN 0 AND 1439), CHECK(end_min BETWEEN 0 AND 1439), CHECK(pause_min BETWEEN 0 AND 720), CHECK(end_min>start_min+pause_min))`,
  `CREATE TABLE IF NOT EXISTS staff_correction_requests (
    id CHAR(32) PRIMARY KEY, user_id VARCHAR(32) NOT NULL, target_type VARCHAR(8) NOT NULL,
    target_id VARCHAR(32) NOT NULL, target_revision INT NOT NULL, work_date CHAR(10) NOT NULL,
    action VARCHAR(8) NOT NULL, reason VARCHAR(500) NOT NULL, state VARCHAR(12) NOT NULL,
    decision_note VARCHAR(500), decided_by VARCHAR(32), created_at VARCHAR(32) NOT NULL, updated_at VARCHAR(32) NOT NULL,
    UNIQUE(user_id,target_type,target_id,target_revision), INDEX staff_correction_queue(state,created_at),
    FOREIGN KEY(user_id) REFERENCES users(id), FOREIGN KEY(decided_by) REFERENCES users(id),
    CHECK(target_type IN ('work','receipt')), CHECK(action IN ('edit','cancel')),
    CHECK(state IN ('pending','reviewed','declined')), CHECK(target_revision>=1))`,
  `CREATE TABLE IF NOT EXISTS whatsapp_template_drafts (
    kind VARCHAR(32) NOT NULL, locale CHAR(2) NOT NULL, message VARCHAR(1024) NOT NULL,
    state VARCHAR(14) NOT NULL, revision INT NOT NULL, updated_at VARCHAR(32) NOT NULL,
    PRIMARY KEY(kind,locale), CHECK(state IN ('draft','pending_review')), CHECK(revision>=1))`,
  `CREATE TABLE IF NOT EXISTS whatsapp_delivery_window (
    id VARCHAR(8) PRIMARY KEY, previous_start_min INT NOT NULL, previous_end_min INT NOT NULL,
    start_min INT NOT NULL, end_min INT NOT NULL, effective_from CHAR(10) NOT NULL,
    revision INT NOT NULL, updated_at VARCHAR(32) NOT NULL,
    CHECK(id='company'), CHECK(previous_start_min>=0 AND previous_start_min<previous_end_min AND previous_end_min<=1439),
    CHECK(start_min>=0 AND start_min<end_min AND end_min<=1439), CHECK(revision>=1))`,
  `CREATE TABLE IF NOT EXISTS whatsapp_event_settings (
    scope_id VARCHAR(32) PRIMARY KEY, disabled_json VARCHAR(512) NOT NULL,
    bestelling_from VARCHAR(32), revision INT NOT NULL, updated_at VARCHAR(32) NOT NULL,
    CHECK(revision>=1))`,
  `CREATE TABLE IF NOT EXISTS whatsapp_weekly_missing (
    id VARCHAR(8) PRIMARY KEY, previous_weekday INT NOT NULL, previous_clock CHAR(5) NOT NULL,
    weekday INT NOT NULL, clock CHAR(5) NOT NULL, effective_from CHAR(10) NOT NULL,
    revision INT NOT NULL, updated_at VARCHAR(32) NOT NULL,
    CHECK(id='company'), CHECK(previous_weekday BETWEEN 1 AND 7), CHECK(weekday BETWEEN 1 AND 7), CHECK(revision>=1))`,
  `CREATE TABLE IF NOT EXISTS whatsapp_manager_summaries (
    id VARCHAR(8) PRIMARY KEY, previous_enabled TINYINT NOT NULL, previous_weekday INT NOT NULL, previous_clock CHAR(5) NOT NULL,
    enabled TINYINT NOT NULL, weekday INT NOT NULL, clock CHAR(5) NOT NULL, effective_from CHAR(10) NOT NULL,
    revision INT NOT NULL, updated_at VARCHAR(32) NOT NULL,
    CHECK((id='daily' AND previous_weekday=0 AND weekday=0) OR (id='weekly' AND previous_weekday BETWEEN 1 AND 7 AND weekday BETWEEN 1 AND 7)),
    CHECK(previous_enabled IN (0,1)), CHECK(enabled IN (0,1)), CHECK(revision>=1))`,
  `CREATE TABLE IF NOT EXISTS receipt_corrections (
    id CHAR(32) PRIMARY KEY, receipt_id VARCHAR(32) NOT NULL, receipt_revision INT NOT NULL,
    action VARCHAR(8) NOT NULL, original_json TEXT NOT NULL, change_json TEXT NOT NULL,
    state VARCHAR(12) NOT NULL, actor_id VARCHAR(32) NOT NULL,
    created_at VARCHAR(32) NOT NULL, updated_at VARCHAR(32) NOT NULL,
    UNIQUE(receipt_id,receipt_revision), INDEX receipt_correction_pending(receipt_id,state),
    FOREIGN KEY(receipt_id) REFERENCES receipts(id), FOREIGN KEY(actor_id) REFERENCES users(id),
    CHECK(action IN ('edit','cancel')), CONSTRAINT receipt_correction_state_allowed CHECK(state IN ('prepared','completed','abandoned')), CHECK(receipt_revision>=1))`,
  `CREATE TABLE IF NOT EXISTS timewax_pilot_snapshots (
    user_id VARCHAR(32) NOT NULL, week_start CHAR(10) NOT NULL, revision INT NOT NULL,
    rows_json TEXT NOT NULL, actor_id VARCHAR(32) NOT NULL, created_at VARCHAR(32) NOT NULL,
    PRIMARY KEY(user_id,week_start,revision), FOREIGN KEY(user_id) REFERENCES users(id),
    FOREIGN KEY(actor_id) REFERENCES users(id), CHECK(revision>=1))`,
  `CREATE TABLE IF NOT EXISTS timewax_observations (
    user_id VARCHAR(32) NOT NULL, source_hash CHAR(64) NOT NULL, observed_at CHAR(24) NOT NULL,
    start_date CHAR(10) NOT NULL, end_date CHAR(10) NOT NULL, payload_json MEDIUMTEXT NOT NULL,
    content_sha256 CHAR(64) NOT NULL, received_at CHAR(24) NOT NULL,
    PRIMARY KEY(user_id,source_hash,observed_at), FOREIGN KEY(user_id) REFERENCES users(id),
    INDEX timewax_observation_range(user_id,source_hash,start_date,end_date), CHECK(start_date<=end_date))`,
  `CREATE TABLE IF NOT EXISTS webhook_events (event_id VARCHAR(512) PRIMARY KEY, received_at VARCHAR(32) NOT NULL,
    message_id VARCHAR(255) NOT NULL, state VARCHAR(16) NOT NULL, provider_timestamp VARCHAR(20) NOT NULL DEFAULT '', INDEX(message_id))`
].map(sql => sql + engine);
