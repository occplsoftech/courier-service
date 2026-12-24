package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.Carrier;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the Shipway courier a DRS holder (delivery user or co-loader) is named after: "Blue Dart - Baner" is Bluedart,
 * "Falcon Courier - Mumbai" is Falcon Courier. Returns null rather than guess: a wrong courier could mark a parcel delivered.
 */
final class ShipwayCourierMatcher {

    /** Words that say "courier company" but not which one. */
    private static final Set<String> GENERIC = Set.of("courier", "couriers", "courrier", "courriers", "courer", "coureir",
            "xpress", "parcel", "logistics", "logistic", "cargo", "service", "services", "the", "shree", "shri",
            "pvt", "ltd", "private", "limited", "com", "co");
    /** Runs of returns: "delivered" there can mean back with the sender. */
    private static final Set<String> RETURNS = Set.of("rto", "rtd");
    private static final int MIN_SHORT_KEY = 3;

    private ShipwayCourierMatcher() {
    }

    /** The one courier {@code holder} is named after, or null when none, or more than one, fits. {@code companyName}'s own entry never fits. */
    static Carrier match(String holder, List<Carrier> carriers, String companyName) {
        List<String> words = words(holder);
        if (words.isEmpty() || words.stream().anyMatch(RETURNS::contains)) {
            return null;
        }
        String own = String.join("", distinctive(words(companyName)));
        Carrier best = null;
        int bestScore = 0;
        boolean tie = false;
        for (Carrier c : carriers) {
            int score = score(words, words(c.name()), own);
            if (score == 0 || score < bestScore) {
                continue;
            }
            tie = score == bestScore && best != null && best.id() != c.id();
            if (score > bestScore) {
                best = c;
                bestScore = score;
            }
        }
        return tie ? null : best;
    }

    /** 0 when the courier's name is not in the holder's; otherwise higher for a longer match, and for the full name over the short one. */
    private static int score(List<String> holder, List<String> carrier, String own) {
        List<String> shortName = distinctive(carrier);
        String shortKey = String.join("", shortName);
        if (shortKey.isEmpty() || shortKey.equals(own)) {
            return 0;
        }
        String fullKey = String.join("", carrier);
        if (find(holder, fullKey) != null) {
            return fullKey.length() * 2 + 1;
        }
        // Without its "Courier"/"Shree"/… the name can be a person's ("Supriya Falcon", "Maruti Lavekar"), so it has to
        // stand next to such a word, or be all there is.
        if (shortName.size() == carrier.size() || shortKey.length() < MIN_SHORT_KEY) {
            return 0;
        }
        int[] at = find(holder, shortKey);
        if (at == null) {
            return 0;
        }
        boolean before = at[0] > 0 && GENERIC.contains(holder.get(at[0] - 1));
        boolean after = at[1] < holder.size() && GENERIC.contains(holder.get(at[1]));
        boolean whole = at[0] == 0 && at[1] == holder.size();
        return before || after || whole ? shortKey.length() * 2 : 0;
    }

    /** Whole words from–to (exclusive) that read as {@code key} when joined ("blue" "dart" is bluedart), or null. */
    private static int[] find(List<String> words, String key) {
        for (int from = 0; from < words.size(); from++) {
            StringBuilder joined = new StringBuilder();
            for (int to = from; to < words.size() && joined.length() < key.length(); to++) {
                joined.append(words.get(to));
                if (joined.toString().equals(key)) {
                    return new int[] {from, to + 1};
                }
            }
        }
        return null;
    }

    private static List<String> distinctive(List<String> words) {
        return words.stream().filter(w -> !GENERIC.contains(w)).toList();
    }

    private static List<String> words(String name) {
        if (name == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String w : name.toLowerCase(Locale.ROOT).replace("express", "xpress").split("[^a-z0-9]+")) {
            if (!w.isEmpty()) {
                out.add(w);
            }
        }
        return out;
    }
}
