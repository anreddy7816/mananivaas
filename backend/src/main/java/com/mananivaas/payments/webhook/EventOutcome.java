package com.mananivaas.payments.webhook;

/** Result of processing one provider event. Retryable failures are signalled by {@link RetryLater}. */
public record EventOutcome(Status status, String note) {

    public enum Status { PROCESSED, IGNORED, NEEDS_REVIEW }

    public static EventOutcome processed(String note) {
        return new EventOutcome(Status.PROCESSED, note);
    }

    public static EventOutcome ignored(String note) {
        return new EventOutcome(Status.IGNORED, note);
    }

    /**
     * Something does not match what we expect (amount, merchant, unknown order...). No money effect is
     * applied; a person must look at it. Thrown so that any partial writes are rolled back.
     */
    public static class NeedsReview extends RuntimeException {
        public NeedsReview(String code) {
            super(code);
        }
    }

    /** A dependency is not there yet (e.g. refund event before our refund row): retry with backoff. */
    public static class RetryLater extends RuntimeException {
        public RetryLater(String code) {
            super(code);
        }
    }
}
