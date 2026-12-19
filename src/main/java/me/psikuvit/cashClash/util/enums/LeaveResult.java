package me.psikuvit.cashClash.util.enums;

/**
 * What leaving the queue did.
 */
public enum LeaveResult {
    NOT_QUEUED,
    LEFT,
    /** A party member other than the owner - refused, the party queues as one. */
    PARTY_MEMBER
}
