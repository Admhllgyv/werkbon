"""Durable, single-tenant ADM work intake. No production credentials are bundled."""
from __future__ import annotations
import unicodedata
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path
import base64, hashlib, hmac, json, os, secrets, sqlite3
from datetime import datetime, timezone

UTC = timezone.utc

def now_iso():
    return datetime.now(UTC).isoformat()

def new_id():
    return secrets.token_hex(16)

def normalize_username(value: str) -> str:
    return unicodedata.normalize('NFC', unicodedata.normalize('NFC', value.strip()).replace('İ','i').lower())


def valid_username(value: str) -> bool:
    return 2 <= len(value) <= 64 and all(
        ch in ' ._-' or unicodedata.category(ch)[0] in 'LMN' for ch in value
    )


def password_hash(password: str) -> str:
    if len(password) < 8 or len(password) > 256:
        raise ValueError('Şifre 8–256 karakter olmalı.')
    salt = secrets.token_bytes(16)
    derived = hashlib.scrypt(password.encode(), salt=salt, n=16384, r=8, p=1, dklen=32)
    return 'scrypt$' + base64.urlsafe_b64encode(salt).decode() + '$' + base64.urlsafe_b64encode(derived).decode()

def password_valid(password: str, stored: str) -> bool:
    try:
        kind, salt, hashed = stored.split('$')
        if kind != 'scrypt' or not 1 <= len(password) <= 256:
            return False
        result = hashlib.scrypt(password.encode(), salt=base64.urlsafe_b64decode(salt), n=16384, r=8, p=1, dklen=32)
        return hmac.compare_digest(result, base64.urlsafe_b64decode(hashed))
    except (ValueError, TypeError):
        return False

def token_hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()

@dataclass(frozen=True)
class Config:
    data_dir: Path
    public_url: str = ''
    secure_cookies: bool = True
    scheduler_enabled: bool = False
    outbound_enabled: bool = False
    whatsapp_token: str = ''
    whatsapp_phone_id: str = ''
    whatsapp_template: str = ''
    whatsapp_language: str = 'tr'
    whatsapp_graph_version: str = 'v27.0'
    whatsapp_app_secret: str = ''
    whatsapp_verify_token: str = ''
    session_days: int = 7

    @classmethod
    def from_env(cls):
        return cls(Path(os.environ.get('ADM_DATA_DIR', './data')).resolve(),
                   os.environ.get('ADM_PUBLIC_URL', '').rstrip('/'),
                   os.environ.get('ADM_INSECURE_LOCAL_COOKIES', '') != '1',
                   os.environ.get('ADM_SCHEDULER_ENABLED', '') == '1',
                   os.environ.get('ADM_OUTBOUND_ENABLED', '') == '1',
                   os.environ.get('WHATSAPP_TOKEN', ''), os.environ.get('WHATSAPP_PHONE_ID', ''),
                   os.environ.get('WHATSAPP_REMINDER_TEMPLATE', ''), os.environ.get('WHATSAPP_LANGUAGE', 'tr'),
                   os.environ.get('WHATSAPP_GRAPH_VERSION', 'v27.0'), os.environ.get('WHATSAPP_APP_SECRET', ''),
                   os.environ.get('WHATSAPP_VERIFY_TOKEN', ''), max(1,min(30,int(os.environ.get('ADM_SESSION_DAYS','7')))))

    @property
    def db_path(self):
        return self.data_dir / 'adm.sqlite3'

    @property
    def receipts_dir(self):
        return self.data_dir / 'receipts'

    @property
    def whatsapp_ready(self):
        return bool(self.outbound_enabled and self.whatsapp_token and self.whatsapp_phone_id
                    and self.whatsapp_template and self.public_url.startswith('https://'))

SCHEMA = '''
CREATE TABLE IF NOT EXISTS users (
 id TEXT PRIMARY KEY, username TEXT NOT NULL COLLATE NOCASE UNIQUE, name TEXT NOT NULL,
 password_hash TEXT NOT NULL, role TEXT NOT NULL CHECK(role IN ('admin','employee')),
 active INTEGER NOT NULL DEFAULT 1, phone TEXT NOT NULL DEFAULT '', whatsapp_opt_in INTEGER NOT NULL DEFAULT 0,
 work_days TEXT NOT NULL DEFAULT '[0,1,2,3,4]', created_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS sessions (hash TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id), expires_at TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS login_attempts (ip TEXT NOT NULL, created_at TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS login_attempts_ip_time ON login_attempts(ip,created_at);
CREATE TABLE IF NOT EXISTS projects (id TEXT PRIMARY KEY, code TEXT NOT NULL, name TEXT NOT NULL, city TEXT NOT NULL DEFAULT '', active INTEGER NOT NULL DEFAULT 1);
CREATE TABLE IF NOT EXISTS assignments (user_id TEXT NOT NULL REFERENCES users(id), project_id TEXT NOT NULL REFERENCES projects(id), PRIMARY KEY(user_id,project_id));
CREATE TABLE IF NOT EXISTS entries (
 id TEXT PRIMARY KEY, client_id TEXT NOT NULL, user_id TEXT NOT NULL REFERENCES users(id), work_date TEXT NOT NULL,
 project_id TEXT NOT NULL REFERENCES projects(id), start TEXT NOT NULL, end TEXT, break_minutes INTEGER NOT NULL DEFAULT 0,
 note TEXT NOT NULL DEFAULT '', status TEXT NOT NULL, revision INTEGER NOT NULL DEFAULT 1,
 rejection_reason TEXT NOT NULL DEFAULT '', created_at TEXT NOT NULL, updated_at TEXT NOT NULL,
 approved_by TEXT, approved_at TEXT, imported_at TEXT, UNIQUE(user_id,client_id)
);
CREATE INDEX IF NOT EXISTS entries_user_day ON entries(user_id,work_date);
CREATE TABLE IF NOT EXISTS receipts (
 id TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id), project_id TEXT REFERENCES projects(id), amount_cents INTEGER,
 receipt_date TEXT, category TEXT NOT NULL DEFAULT '', ocr_text TEXT NOT NULL DEFAULT '', needs_review INTEGER NOT NULL DEFAULT 1,
 confirmed INTEGER NOT NULL DEFAULT 0, status TEXT NOT NULL DEFAULT 'draft', revision INTEGER NOT NULL DEFAULT 1, filename TEXT NOT NULL, mime_type TEXT NOT NULL,
 created_at TEXT NOT NULL, updated_at TEXT NOT NULL, approved_by TEXT, imported_at TEXT
);
CREATE TABLE IF NOT EXISTS entry_receipts (
 entry_id TEXT NOT NULL REFERENCES entries(id), receipt_id TEXT NOT NULL UNIQUE REFERENCES receipts(id), PRIMARY KEY(entry_id,receipt_id)
);
CREATE TABLE IF NOT EXISTS absences (user_id TEXT NOT NULL REFERENCES users(id), work_date TEXT NOT NULL, created_at TEXT NOT NULL, PRIMARY KEY(user_id,work_date));
CREATE TABLE IF NOT EXISTS snoozes (user_id TEXT NOT NULL REFERENCES users(id), work_date TEXT NOT NULL, phase TEXT NOT NULL, until_at TEXT NOT NULL, PRIMARY KEY(user_id,work_date,phase));
CREATE TABLE IF NOT EXISTS reminders (
 id TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id), work_date TEXT NOT NULL, phase TEXT NOT NULL, stage INTEGER NOT NULL,
 due_at TEXT NOT NULL, cycle TEXT NOT NULL DEFAULT 'initial', status TEXT NOT NULL, message_id TEXT, detail TEXT NOT NULL DEFAULT '', resolved INTEGER NOT NULL DEFAULT 0,
 created_at TEXT NOT NULL, updated_at TEXT NOT NULL, UNIQUE(user_id,work_date,phase,stage,cycle)
);
CREATE TABLE IF NOT EXISTS audit (id INTEGER PRIMARY KEY AUTOINCREMENT, actor_id TEXT, action TEXT NOT NULL, entity_id TEXT, created_at TEXT NOT NULL, details TEXT NOT NULL DEFAULT '{}');
CREATE TABLE IF NOT EXISTS webhook_events (event_id TEXT PRIMARY KEY, received_at TEXT NOT NULL);
'''

class Database:
    def __init__(self, config: Config):
        self.config = config
        config.data_dir.mkdir(parents=True, exist_ok=True, mode=0o700)
        config.receipts_dir.mkdir(parents=True, exist_ok=True, mode=0o700)
        with self.connect() as conn:
            conn.executescript(SCHEMA)
            # Additive pilot migrations preserve an already-running preview database.
            if 'revision' not in {r[1] for r in conn.execute('PRAGMA table_info(receipts)')}:
                conn.execute('ALTER TABLE receipts ADD COLUMN revision INTEGER NOT NULL DEFAULT 1')
            if 'cycle' not in {r[1] for r in conn.execute('PRAGMA table_info(reminders)')}:
                conn.execute('BEGIN IMMEDIATE')
                try:
                    conn.execute('ALTER TABLE reminders RENAME TO reminders_legacy')
                    body=SCHEMA.split('CREATE TABLE IF NOT EXISTS reminders (',1)[1].split(');',1)[0]
                    conn.execute('CREATE TABLE reminders ('+body+')')
                    columns=[r[1] for r in conn.execute('PRAGMA table_info(reminders_legacy)')]
                    names=','.join(columns)
                    conn.execute('INSERT INTO reminders('+names+') SELECT '+names+' FROM reminders_legacy')
                    conn.execute('DROP TABLE reminders_legacy')
                    conn.commit()
                except BaseException:
                    conn.rollback()
                    raise

    @contextmanager
    def connect(self):
        conn = sqlite3.connect(self.config.db_path, timeout=15, isolation_level=None)
        conn.row_factory = sqlite3.Row
        conn.execute('PRAGMA foreign_keys=ON')
        conn.execute('PRAGMA journal_mode=WAL')
        conn.execute('PRAGMA busy_timeout=15000')
        try:
            yield conn
        finally:
            conn.close()

    @contextmanager
    def transaction(self):
        with self.connect() as conn:
            conn.execute('BEGIN IMMEDIATE')
            try:
                yield conn
                conn.commit()
            except BaseException:
                conn.rollback()
                raise

    def audit(self, conn, actor, action, entity, detail=None):
        conn.execute('INSERT INTO audit(actor_id,action,entity_id,created_at,details) VALUES(?,?,?,?,?)',
                     (actor,action,entity,now_iso(),json.dumps(detail or {},ensure_ascii=False)))

    def create_admin(self, username, name, password):
        username = normalize_username(username)
        if not valid_username(username):
            raise ValueError('Kullanıcı adı gerekli (en fazla 64 karakter).')
        with self.transaction() as c:
            if c.execute("SELECT 1 FROM users WHERE role='admin'").fetchone():
                raise ValueError('Yönetici zaten var. Yeni kullanıcıyı yönetici panelinden ekleyin.')
            uid = new_id()
            c.execute('INSERT INTO users(id,username,name,password_hash,role,created_at) VALUES(?,?,?,?,?,?)',
                      (uid,username,name.strip(),password_hash(password),'admin',now_iso()))
            self.audit(c,uid,'bootstrap_admin',uid)
        return uid
