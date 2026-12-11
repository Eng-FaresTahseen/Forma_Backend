package com.ft.forma.ai;

/** Why a provider call failed, in terms the router can act on. */
public enum FailureKind {
    /** HTTP 429 / quota. Rest this model for a while, try the next one. */
    RATE_LIMITED,
    /** Bad/revoked key, no credit, no access. Rest the whole provider for longer. */
    AUTH,
    /** Timeout, network error, 5xx. Retry shortly, then move on. */
    TRANSIENT,
    /** The request or model name is wrong for this model. Move on. */
    BAD_REQUEST,
    /** The vendor refused the content (safety). Not retried elsewhere. */
    BLOCKED,
    /** 2xx answer that could not be read or had no text. */
    INVALID_RESPONSE
}
