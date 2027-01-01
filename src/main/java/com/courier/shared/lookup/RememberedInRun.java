package com.courier.shared.lookup;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * On a Spring Data repository of set-up data (pincodes, zones, rate cards, charges): inside {@link LookupRun#during}, a lookup
 * already made with the same arguments is answered from memory. Outside such a run the repository works as always.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface RememberedInRun {
}
