package io.github.joeyzhou.omi.memory;

/**
 * Deterministic state transitions for idempotent offline audio sync jobs.
 */
public enum SyncJobStatus {
    UPLOADED,
    TRANSCRIBING,
    EXTRACTING,
    COMPLETED,
    FAILED;

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED;
    }

    public boolean isRecoverable() {
        return this == UPLOADED || this == TRANSCRIBING || this == EXTRACTING;
    }
}
