package com.onboardingdesk.crm;

/**
 * Everything that can go wrong talking to the CRM. Messages never hold the token, a contact's details or a tax rate.
 */
public class CrmException extends RuntimeException {
    public CrmException(String message) {
        super(message);
    }

    public CrmException(String message, Throwable cause) {
        super(message, cause);
    }

    /** The CRM is down, busy, over its daily limit, or rejected our token: nothing was written. */
    public static class Unavailable extends CrmException {
        public Unavailable(String message) {
            super(message);
        }

        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 404 from the CRM. */
    public static class NotFound extends CrmException {
        public NotFound(String message) {
            super(message);
        }
    }

    /** 412: the record changed since the version we sent. */
    public static class VersionMismatch extends CrmException {
        private final String changedBy;
        private final String changedAt;
        private final Integer currentVersion;

        public VersionMismatch(String changedBy, String changedAt, Integer currentVersion) {
            super("The record changed since the version we sent.");
            this.changedBy = changedBy;
            this.changedAt = changedAt;
            this.currentVersion = currentVersion;
        }

        public String changedBy() {
            return changedBy;
        }

        public String changedAt() {
            return changedAt;
        }

        public Integer currentVersion() {
            return currentVersion;
        }
    }

    /** A write that timed out (504, or no answer): it may or may not have been applied. */
    public static class WriteTimeout extends CrmException {
        public WriteTimeout(String message) {
            super(message);
        }
    }

    /** The CRM refused our request as malformed (400, 422, 428): a bug on our side. */
    public static class Rejected extends CrmException {
        public Rejected(String message) {
            super(message);
        }
    }

    /** This request has spent the CRM calls it is allowed. Thrown before the call is made. */
    public static class BudgetExceeded extends CrmException {
        public BudgetExceeded(int limit) {
            super("This request may make at most " + limit + " CRM calls.");
        }
    }
}
