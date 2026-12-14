-- Core omi-ai relational schema (MySQL 8.4, UTF8MB4)

CREATE TABLE omi_user (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    display_name VARCHAR(128) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_omi_user_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE omi_device (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    device_uid VARCHAR(128) NOT NULL,
    name VARCHAR(128) NOT NULL,
    hardware_type VARCHAR(32) NOT NULL DEFAULT 'omi_pendant',
    codec_id INT NOT NULL DEFAULT 20,
    battery_level TINYINT NULL,
    last_seen_at TIMESTAMP(3) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_omi_device_user_uid (user_id, device_uid),
    KEY idx_omi_device_user (user_id),
    CONSTRAINT fk_omi_device_user FOREIGN KEY (user_id) REFERENCES omi_user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE omi_conversation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    device_id VARCHAR(128) NULL,
    source VARCHAR(32) NOT NULL DEFAULT 'omi_ble',
    language VARCHAR(16) NOT NULL DEFAULT 'zh',
    title VARCHAR(255) NOT NULL DEFAULT '',
    summary TEXT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    audio_path VARCHAR(512) NULL,
    duration_ms BIGINT NOT NULL DEFAULT 0,
    started_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    ended_at TIMESTAMP(3) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_omi_conversation_user_started (user_id, started_at DESC),
    CONSTRAINT fk_omi_conversation_user FOREIGN KEY (user_id) REFERENCES omi_user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE omi_speaker_profile (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    name VARCHAR(128) NOT NULL,
    embedding_json MEDIUMTEXT NULL,
    sample_count INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_omi_speaker_user (user_id),
    CONSTRAINT fk_omi_speaker_user FOREIGN KEY (user_id) REFERENCES omi_user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE omi_transcript_segment (
    id BIGINT NOT NULL AUTO_INCREMENT,
    conversation_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    seq_no INT NOT NULL,
    speaker_id BIGINT NULL,
    speaker_label VARCHAR(64) NOT NULL DEFAULT 'Speaker 0',
    is_user BOOLEAN NOT NULL DEFAULT FALSE,
    text TEXT NOT NULL,
    start_ms BIGINT NOT NULL DEFAULT 0,
    end_ms BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_omi_segment_conv_seq (conversation_id, seq_no),
    KEY idx_omi_segment_user (user_id),
    CONSTRAINT fk_omi_segment_conversation FOREIGN KEY (conversation_id) REFERENCES omi_conversation (id) ON DELETE CASCADE,
    CONSTRAINT fk_omi_segment_user FOREIGN KEY (user_id) REFERENCES omi_user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE omi_action_item (
    id BIGINT NOT NULL AUTO_INCREMENT,
    conversation_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    description VARCHAR(512) NOT NULL,
    completed BOOLEAN NOT NULL DEFAULT FALSE,
    due_at TIMESTAMP(3) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_omi_action_conv (conversation_id),
    KEY idx_omi_action_user (user_id, completed),
    CONSTRAINT fk_omi_action_conversation FOREIGN KEY (conversation_id) REFERENCES omi_conversation (id) ON DELETE CASCADE,
    CONSTRAINT fk_omi_action_user FOREIGN KEY (user_id) REFERENCES omi_user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE omi_sync_job (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    device_id VARCHAR(128) NOT NULL,
    sequence_id VARCHAR(128) NOT NULL,
    codec_id INT NOT NULL DEFAULT 0,
    sample_rate INT NOT NULL DEFAULT 16000,
    language VARCHAR(16) NOT NULL DEFAULT 'zh',
    audio_path VARCHAR(512) NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'UPLOADED',
    attempt_count INT NOT NULL DEFAULT 0,
    conversation_id BIGINT NULL,
    lease_until TIMESTAMP(3) NULL,
    last_error VARCHAR(512) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_omi_sync_device_sequence (device_id, sequence_id),
    KEY idx_omi_sync_status_lease (status, lease_until),
    KEY idx_omi_sync_user (user_id),
    CONSTRAINT fk_omi_sync_user FOREIGN KEY (user_id) REFERENCES omi_user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
