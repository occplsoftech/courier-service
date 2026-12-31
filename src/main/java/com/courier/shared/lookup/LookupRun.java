package com.courier.shared.lookup;

import com.courier.shared.company.CompanyContext;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * One run that prices many bookings with the same set-up data. While it lasts, repositories marked {@link RememberedInRun}
 * look each thing up once. It belongs to the current thread and ends with the call, so nothing is ever kept for the next
 * request. Only for work that does not itself change the set-up data: such a change would not be seen until the run ends.
 */
public final class LookupRun {

    private static final ThreadLocal<Map<Key, Object>> ANSWERS = new ThreadLocal<>();

    /** {@code repository} too: many repositories inherit the very same method, with a different kind of row behind it. */
    private record Key(Class<?> repository, Method method, List<Object> arguments, Optional<UUID> company) {
    }

    /** A lookup that may fail like the repository call behind it. */
    interface Lookup {
        Object get() throws Throwable;
    }

    private LookupRun() {
    }

    /** Runs {@code work}, looking each thing up once. Inside another run it joins that one. */
    public static <T> T during(Supplier<T> work) {
        if (ANSWERS.get() != null) {
            return work.get();
        }
        ANSWERS.set(new HashMap<>());
        try {
            return work.get();
        } finally {
            ANSWERS.remove();
        }
    }

    static boolean active() {
        return ANSWERS.get() != null;
    }

    /** The remembered answer of this call, or {@code lookup}'s. A list is handed out as a copy: a caller may sort its own. */
    static Object answer(Class<?> repository, Method method, Object[] arguments, Lookup lookup) throws Throwable {
        Map<Key, Object> answers = ANSWERS.get();
        Key key = new Key(repository, method, new ArrayList<>(Arrays.asList(arguments)), CompanyContext.getCompanyId());
        Object found = answers.get(key);
        if (found == null) {
            found = lookup.get();
            if (found != null) {
                answers.put(key, found);
            }
        }
        return found instanceof List<?> list ? new ArrayList<>(list) : found;
    }
}
