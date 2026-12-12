package com.courier.modules.vendorbilling.domain;

/** A box found wrong when a vendor hub checks a manifest in. */
public enum BoxExceptionKind {
    /** On the manifest, not scanned in. */
    SHORT,
    /** Scanned in, not on the manifest. */
    EXCESS
}
