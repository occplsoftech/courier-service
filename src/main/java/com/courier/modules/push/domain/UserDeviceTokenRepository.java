package com.courier.modules.push.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

/**
 * Native writes on purpose: the token is unique across every company and soft-deleted rows stay, so registering a
 * token again (same phone, maybe another user or company) must revive and move the one row, which the entity's own
 * filtered queries never see. {@code INSERT ... ON DUPLICATE KEY UPDATE} also makes two quick registrations of the same
 * token safe.
 */
public interface UserDeviceTokenRepository extends JpaRepository<UserDeviceToken, UUID> {

    @Modifying
    @Query(value = """
            INSERT INTO user_device_tokens (id, company_id, user_id, token, platform, app, last_seen_at,
                                            created_at, created_by, updated_at, updated_by, deleted, version)
            VALUES (:id, :companyId, :userId, :token, :platform, :app, :now, :now, :userId, :now, :userId, FALSE, 0)
            ON DUPLICATE KEY UPDATE company_id = VALUES(company_id), user_id = VALUES(user_id),
                                    platform = VALUES(platform), app = VALUES(app), last_seen_at = VALUES(last_seen_at),
                                    updated_at = VALUES(updated_at), updated_by = VALUES(updated_by),
                                    deleted = FALSE, deleted_at = NULL, deleted_by = NULL, version = version + 1
            """, nativeQuery = true)
    int upsert(@Param("id") byte[] id, @Param("companyId") byte[] companyId, @Param("userId") byte[] userId,
               @Param("token") String token, @Param("platform") String platform, @Param("app") String app,
               @Param("now") Timestamp now);

    /** Logout: only the caller's own token. */
    @Modifying
    @Query(value = """
            UPDATE user_device_tokens SET deleted = TRUE, deleted_at = :now, deleted_by = :userId, updated_at = :now,
                                          version = version + 1
            WHERE token = :token AND user_id = :userId AND deleted = FALSE
            """, nativeQuery = true)
    int softDeleteOwn(@Param("token") String token, @Param("userId") byte[] userId, @Param("now") Timestamp now);

    /** FCM says the token is no longer valid (app uninstalled, data cleared). */
    @Modifying
    @Query(value = """
            UPDATE user_device_tokens SET deleted = TRUE, deleted_at = :now, updated_at = :now, version = version + 1
            WHERE token = :token AND deleted = FALSE
            """, nativeQuery = true)
    int softDeleteInvalid(@Param("token") String token, @Param("now") Timestamp now);

    /** Explicit company and user, so it works off a request too (async listeners have no company filter on). */
    @Query("select t.token from UserDeviceToken t where t.companyId = :companyId and t.userId = :userId")
    List<String> findTokens(@Param("companyId") UUID companyId, @Param("userId") UUID userId);
}
