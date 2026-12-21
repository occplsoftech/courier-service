package com.courier.modules.push.domain;

import com.courier.CourierApplication;
import com.courier.shared.domain.TimeOrderedUuid;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V281 and the native upsert / soft deletes against a real MySQL. Runs only when a datasource is given, e.g.
 * {@code mvn -Dtest=UserDeviceTokenRepositoryIT -Dspring.datasource.url=jdbc:mysql://127.0.0.1:3407/db ... test}.
 * Rolled back.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class UserDeviceTokenRepositoryIT {

    @Autowired
    private UserDeviceTokenRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    private static byte[] b(UUID id) {
        return TimeOrderedUuid.toBytes(id);
    }

    private static Timestamp now() {
        return Timestamp.from(Instant.now());
    }

    @Test
    void tokenMovesBetweenUsersAndIsRevived() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        UUID company = UUID.randomUUID();
        UUID otherCompany = UUID.randomUUID();
        UUID boy = UUID.randomUUID();
        UUID nextBoy = UUID.randomUUID();
        String token = "it-" + UUID.randomUUID();

        repository.upsert(b(TimeOrderedUuid.generate()), b(company), b(boy), token, "ANDROID", "SAARTHI", now());
        repository.upsert(b(TimeOrderedUuid.generate()), b(company), b(boy), token, "ANDROID", "SAARTHI", now());
        assertThat(repository.findTokens(company, boy)).containsExactly(token);

        // Another person signs in on the same phone, in another company: one row, moved.
        repository.upsert(b(TimeOrderedUuid.generate()), b(otherCompany), b(nextBoy), token, "ANDROID", "SAARTHI", now());
        assertThat(repository.findTokens(company, boy)).isEmpty();
        assertThat(repository.findTokens(otherCompany, nextBoy)).containsExactly(token);
        assertThat(jdbc.queryForObject("select count(*) from user_device_tokens where token = ?", Integer.class, token))
                .isEqualTo(1);

        // Logout by someone else does nothing; by the owner it soft-deletes.
        assertThat(repository.softDeleteOwn(token, b(boy), now())).isZero();
        assertThat(repository.softDeleteOwn(token, b(nextBoy), now())).isEqualTo(1);
        assertThat(repository.findTokens(otherCompany, nextBoy)).isEmpty();

        // Registering again revives it.
        repository.upsert(b(TimeOrderedUuid.generate()), b(otherCompany), b(nextBoy), token, "IOS", null, now());
        assertThat(repository.findTokens(otherCompany, nextBoy)).containsExactly(token);

        assertThat(repository.softDeleteInvalid(token, now())).isEqualTo(1);
        assertThat(repository.findTokens(otherCompany, nextBoy)).isEmpty();
    }
}
