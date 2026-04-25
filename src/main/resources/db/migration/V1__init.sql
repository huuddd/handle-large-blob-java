CREATE TABLE files (
  file_id      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id      TEXT NOT NULL,
  filename     TEXT NOT NULL,
  size_bytes   BIGINT NOT NULL,
  content_type TEXT NOT NULL,
  storage_key  TEXT NOT NULL UNIQUE,
  upload_id    TEXT,                    -- multipart upload session ID từ MinIO
  status       TEXT NOT NULL CHECK (status IN ('PENDING','UPLOADING','COMPLETED','FAILED')),
  created_at   TIMESTAMPTZ DEFAULT now(),
  updated_at   TIMESTAMPTZ DEFAULT now()
);

CREATE TABLE upload_parts (
  file_id     UUID REFERENCES files(file_id) ON DELETE CASCADE,
  part_number INT NOT NULL,
  etag        TEXT NOT NULL,
  uploaded_at TIMESTAMPTZ DEFAULT now(),
  PRIMARY KEY (file_id, part_number)
);

CREATE INDEX idx_files_status_updated ON files(status, updated_at);
CREATE INDEX idx_files_storage_key    ON files(storage_key);

CREATE OR REPLACE FUNCTION update_updated_at()
RETURNS TRIGGER AS $$ BEGIN NEW.updated_at = now(); RETURN NEW; END; $$ LANGUAGE plpgsql;

CREATE TRIGGER files_updated_at BEFORE UPDATE ON files
  FOR EACH ROW EXECUTE FUNCTION update_updated_at();
