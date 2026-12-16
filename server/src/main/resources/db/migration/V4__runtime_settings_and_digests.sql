-- Schema additions: runtime hot-configurable LLM/ASR overrides and persisted daily/weekly memory digests.

CREATE TABLE IF NOT EXISTS omi_runtime_setting (
    setting_key     VARCHAR(64) PRIMARY KEY,
    setting_value   VARCHAR(1024) NOT NULL DEFAULT '',
    updated_at      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS omi_memory_digest (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id             BIGINT NOT NULL,
    space_id            BIGINT NULL,
    period_type         VARCHAR(16) NOT NULL,
    period_start        TIMESTAMP(3) NOT NULL,
    period_end          TIMESTAMP(3) NOT NULL,
    title               VARCHAR(256) NOT NULL,
    content_md          MEDIUMTEXT NOT NULL,
    conversation_count  INT NOT NULL DEFAULT 0,
    open_action_count   INT NOT NULL DEFAULT 0,
    created_at          TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX idx_omi_digest_user_space (user_id, space_id, created_at),
    CONSTRAINT fk_omi_digest_user FOREIGN KEY (user_id) REFERENCES omi_user(id) ON DELETE CASCADE,
    CONSTRAINT fk_omi_digest_space FOREIGN KEY (space_id) REFERENCES omi_space(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
