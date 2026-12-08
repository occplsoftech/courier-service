package com.courier.modules.tracking.application;

import com.courier.modules.tracking.domain.DutySessionRepository;
import com.courier.modules.tracking.domain.PlaceNamePort;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Finds the address of an In or Out that came without one: the website has no lookup of its own, the app sends its own.
 * At most one lookup per run, as the free service allows one a second and all jobs share one thread. It is told a
 * position, nothing about the person.
 */
@Component
@RequiredArgsConstructor
public class PlaceNameJob {

    private static final Duration BACK = Duration.ofDays(2);
    private static final int REMEMBERED = 5000;
    private static final int LONGEST = 500;

    private final DutySessionRepository sessions;
    private final PlaceNamePort placeNames;

    /** By position to about 10 m, so one office is asked for once. A miss is remembered too, or it would be asked for forever. */
    private final Map<String, Optional<String>> known = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Optional<String>> eldest) {
            return size() > REMEMBERED;
        }
    };

    @Scheduled(fixedDelayString = "5000", initialDelayString = "60000")
    public void run() {
        Instant since = Instant.now().minus(BACK);
        boolean asked = false;
        for (DutySessionRepository.Position p : sessions.findWithoutAddress(since)) {
            String key = near(p.getLat()) + "," + near(p.getLng());
            if (!known.containsKey(key)) {
                if (asked) {
                    continue;
                }
                asked = true;
                known.put(key, placeNames.addressAt(p.getLat(), p.getLng())
                        .map(a -> a.length() > LONGEST ? a.substring(0, LONGEST) : a));
            }
            known.get(key).ifPresent(address -> {
                sessions.saveInAddress(since, p.getLat(), p.getLng(), address);
                sessions.saveOutAddress(since, p.getLat(), p.getLng(), address);
            });
        }
    }

    private static String near(BigDecimal degrees) {
        return degrees.setScale(4, RoundingMode.HALF_UP).toPlainString();
    }
}
