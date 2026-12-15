-- Schema additions: speaker embedding persistence, meeting PDF attachments, and Omi Glass vision frames.

ALTER TABLE omi_transcript_segment
    ADD COLUMN embedding_json MEDIUMTEXT NULL AFTER end_ms;

ALTER TABLE omi_speaker_profile
    ADD COLUMN is_anonymous BOOLEAN NOT NULL DEFAULT FALSE AFTER sample_count,
    ADD UNIQUE KEY uk_omi_speaker_user_name (user_id, name);

CREATE TABLE omi_attachment (
    id BIGINT NOT NULL AUTO_INCREMENT,
    conversation_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    content_type VARCHAR(128) NOT NULL DEFAULT 'application/pdf',
    file_size BIGINT NOT NULL DEFAULT 0,
    storage_path VARCHAR(512) NOT NULL,
    page_count INT NOT NULL DEFAULT 0,
    extracted_text MEDIUMTEXT NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_omi_attachment_conv (conversation_id),
    KEY idx_omi_attachment_user (user_id),
    CONSTRAINT fk_omi_attachment_conversation FOREIGN KEY (conversation_id) REFERENCES omi_conversation (id) ON DELETE CASCADE,
    CONSTRAINT fk_omi_attachment_user FOREIGN KEY (user_id) REFERENCES omi_user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE omi_vision_frame (
    id BIGINT NOT NULL AUTO_INCREMENT,
    conversation_id BIGINT NULL,
    user_id BIGINT NOT NULL,
    device_id VARCHAR(128) NOT NULL,
    storage_path VARCHAR(512) NOT NULL,
    byte_size INT NOT NULL DEFAULT 0,
    scene_caption TEXT NULL,
    captured_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_omi_vision_conv (conversation_id, captured_at ASC),
    KEY idx_omi_vision_user (user_id, captured_at DESC),
    CONSTRAINT fk_omi_vision_conversation FOREIGN KEY (conversation_id) REFERENCES omi_conversation (id) ON DELETE SET NULL,
    CONSTRAINT fk_omi_vision_user FOREIGN KEY (user_id) REFERENCES omi_user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
