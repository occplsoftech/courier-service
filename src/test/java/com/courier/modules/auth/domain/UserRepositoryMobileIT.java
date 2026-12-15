package com.courier.modules.auth.domain;

import com.courier.CourierApplication;
import com.courier.shared.domain.TimeOrderedUuid;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link UserRepository#findActiveByMobileDigits} against a real MySQL: matches by the last ten digits of
 * {@code mobile}, or of {@code phone} while the mobile is empty, only within the given company, only active and not-deleted users.
 *
 * <p>An "IT" like {@code SessionServiceConcurrencyIT}: needs a reachable MySQL, so Surefire's default pattern does
 * not run it. Run with {@code mvn -Dtest=UserRepositoryMobileIT test}. Uses throwaway company ids (users carries
 * no foreign key to companies) and leaves its rows behind under a random number block.
 */
@SpringBootTest(classes = CourierApplication.class)
class UserRepositoryMobileIT {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void matchesMobileAndPhoneByDigitsWithinCompanyOnly() {
        UUID companyA = UUID.randomUUID();
        UUID companyB = UUID.randomUUID();
        // Random 8-digit tail keeps repeated runs against the same database independent.
        String tail = String.format("%08d", (long) (Math.random() * 100_000_000L));
        String mobileDigits = "98" + tail;
        String phoneDigits = "97" + tail;

        UUID viaMobile = insert(companyA, "+91 " + mobileDigits.substring(0, 5) + " " + mobileDigits.substring(5),
                null, "ACTIVE", false);
        UUID viaPhone = insert(companyA, null, "0" + phoneDigits.substring(0, 5) + " " + phoneDigits.substring(5),
                "ACTIVE", false);
        insert(companyB, "+91 " + mobileDigits, null, "ACTIVE", false);
        insert(companyA, mobileDigits.substring(0, 5) + "-" + mobileDigits.substring(5), null, "INACTIVE", false);
        insert(companyA, mobileDigits, null, "ACTIVE", true);

        List<User> byMobile = userRepository.findActiveByMobileDigits(companyA, mobileDigits);
        assertThat(byMobile).extracting(User::getId).containsExactly(viaMobile);

        List<User> byPhone = userRepository.findActiveByMobileDigits(companyA, phoneDigits);
        assertThat(byPhone).extracting(User::getId).containsExactly(viaPhone);

        assertThat(userRepository.findActiveByMobileDigits(companyB, phoneDigits)).isEmpty();
    }

    @Test
    void phoneCountsOnlyWhileMobileIsEmpty() {
        UUID company = UUID.randomUUID();
        String tail = String.format("%08d", (long) (Math.random() * 100_000_000L));
        String oldPhone = "96" + tail;
        String newMobile = "95" + tail;
        // Provisioned with a phone, then given a new mobile on Edit User: the new mobile signs in, the old phone not.
        UUID user = insert(company, newMobile, oldPhone, "ACTIVE", false);

        assertThat(userRepository.findActiveByMobileDigits(company, newMobile)).extracting(User::getId).containsExactly(user);
        assertThat(userRepository.findActiveByMobileDigits(company, oldPhone)).isEmpty();
    }

    private UUID insert(UUID companyId, String mobile, String phone, String status, boolean deleted) {
        UUID id = TimeOrderedUuid.generate();
        jdbcTemplate.update("""
                INSERT INTO users
                    (id, company_id, email, password_hash, first_name, last_name, status,
                     email_verified, mobile, phone, deleted, created_at, updated_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,
                TimeOrderedUuid.toBytes(id), TimeOrderedUuid.toBytes(companyId),
                "mobile-it-" + id + "@mobile-it.local",
                "$2a$12$placeholderPlaceholderPlaceholderPlaceholderPlacehol",
                "Mobile", "It", status, false, mobile, phone, deleted,
                Timestamp.from(Instant.now()), Timestamp.from(Instant.now()));
        return id;
    }
}
