package com.whattocook.user.demo;

/** A demo account stays quarantined until its previous session's data has been reset. */
public interface DemoAccountResetter {

    /**
     * Runs under the demo account's database row lock. Return only after transactional database
     * cleanup and any external cleanup have succeeded. Throw on failure to leave it quarantined.
     * The operation must be safe to retry.
     */
    void reset(long userId);
}
