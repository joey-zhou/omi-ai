package io.github.joeyzhou.omi.memory;

/**
 * Distributed lease lock abstraction preventing duplicate concurrent execution of offline sync jobs.
 */
public interface SyncLeaseStore {

    boolean tryAcquire(String leaseKey, String ownerToken, long leaseMs);

    boolean renew(String leaseKey, String ownerToken, long leaseMs);

    void release(String leaseKey, String ownerToken);
}
