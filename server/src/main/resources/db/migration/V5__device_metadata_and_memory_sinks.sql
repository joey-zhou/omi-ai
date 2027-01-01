-- Schema additions: paired device custom metadata (nickname, default language, tags)
-- and pluggable Memory Sink rules with delivery tracking (v0.5.0).

ALTER TABLE omi_device
    ADD COLUMN custom_name VARCHAR(128) NULL AFTER name,
    ADD COLUMN default_language VARCHAR(16) NOT NULL DEFAULT 'zh' AFTER codec_id,
    ADD COLUMN tags_json VARCHAR(512) NOT NULL DEFAULT '[]' AFTER default_language,
    ADD COLUMN updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) AFTER created_at;

CREATE TABLE IF NOT EXISTS omi_memory_sink (
    id                  BIGINT NOT NULL AUTO_INCREMENT,
    user_id             BIGINT NOT NULL,
    space_id            BIGINT NULL,
    name                VARCHAR(128) NOT NULL,
    sink_type           VARCHAR(32) NOT NULL,
    endpoint_url        VARCHAR(1024) NULL,
    secret              VARCHAR(256) NULL,
    match_device_uid    VARCHAR(128) NULL,
    match_tag           VARCHAR(64) NULL,
    min_segments        INT NOT NULL DEFAULT 0,
    include_transcript  BOOLEAN NOT NULL DEFAULT FALSE,
    max_retries         INT NOT NULL DEFAULT 3,
    enabled             BOOLEAN NOT NULL DEFAULT TRUE,
    last_status         VARCHAR(32) NULL,
    last_attempt_at     TIMESTAMP(3) NULL,
    last_error          VARCHAR(512) NULL,
    created_at          TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at          TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    INDEX idx_omi_sink_user_space (user_id, space_id, enabled),
    CONSTRAINT fk_omi_sink_user FOREIGN KEY (user_id) REFERENCES omi_user (id) ON DELETE CASCADE,
    CONSTRAINT fk_omi_sink_space FOREIGN KEY (space_id) REFERENCES omi_space (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
