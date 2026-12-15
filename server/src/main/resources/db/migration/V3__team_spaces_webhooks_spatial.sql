-- Schema additions: shared team spaces with RBAC, conference-room 360-degree DOA azimuths,
-- and multi-platform action-item webhook subscriptions (WeCom, Feishu, DingTalk, Slack).

CREATE TABLE IF NOT EXISTS omi_space (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    name            VARCHAR(128) NOT NULL,
    description     VARCHAR(512) NULL,
    owner_user_id   BIGINT NOT NULL,
    created_at      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    INDEX idx_omi_space_owner (owner_user_id),
    CONSTRAINT fk_omi_space_owner FOREIGN KEY (owner_user_id) REFERENCES omi_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS omi_space_member (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    space_id        BIGINT NOT NULL,
    user_id         BIGINT NOT NULL,
    role            VARCHAR(16) NOT NULL DEFAULT 'VIEWER',
    created_at      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_omi_space_member (space_id, user_id),
    INDEX idx_omi_space_member_user (user_id),
    CONSTRAINT fk_omi_space_member_space FOREIGN KEY (space_id) REFERENCES omi_space(id) ON DELETE CASCADE,
    CONSTRAINT fk_omi_space_member_user FOREIGN KEY (user_id) REFERENCES omi_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE omi_conversation
    ADD COLUMN space_id BIGINT NULL AFTER user_id,
    ADD INDEX idx_omi_conv_space_started (space_id, started_at),
    ADD CONSTRAINT fk_omi_conv_space FOREIGN KEY (space_id) REFERENCES omi_space(id) ON DELETE SET NULL;

ALTER TABLE omi_transcript_segment
    ADD COLUMN doa_angle_deg INT NULL AFTER end_ms;

CREATE TABLE IF NOT EXISTS omi_webhook_subscription (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id         BIGINT NOT NULL,
    space_id        BIGINT NULL,
    name            VARCHAR(128) NOT NULL,
    platform        VARCHAR(32) NOT NULL,
    endpoint_url    VARCHAR(1024) NOT NULL,
    secret          VARCHAR(256) NULL,
    enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    INDEX idx_omi_webhook_user_space (user_id, space_id, enabled),
    CONSTRAINT fk_omi_webhook_user FOREIGN KEY (user_id) REFERENCES omi_user(id) ON DELETE CASCADE,
    CONSTRAINT fk_omi_webhook_space FOREIGN KEY (space_id) REFERENCES omi_space(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
