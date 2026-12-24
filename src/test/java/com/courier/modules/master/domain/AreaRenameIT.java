package com.courier.modules.master.domain;

import com.courier.CourierApplication;
import com.courier.modules.master.application.GeographyAutoResolver;
import com.courier.modules.master.application.PincodeAreaService;
import com.courier.modules.master.application.port.PincodePostalLookupProvider.PostOffice;
import com.courier.shared.exception.DuplicateResourceException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Renaming an area from a pincode's page, against a real MySQL with every migration applied.
 *
 * <p>Needs a reachable MySQL and Redis, so Surefire's default pattern does not run it: {@code mvn -Dtest=AreaRenameIT test}.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@WithMockUser(roles = "COMPANY_ADMIN")
class AreaRenameIT {

    @Autowired
    private PincodeAreaService pincodeAreas;
    @Autowired
    private GeographyAutoResolver resolver;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aRenamedAreaShowsItsNewNameAndIsStillTheOneThePostalDirectoryMeans() {
        List<byte[]> pincodes = jdbc.query("SELECT p.id FROM master_pincodes p JOIN master_pincode_areas l ON l.pincode_id = p.id "
                + "WHERE p.deleted = FALSE AND l.deleted = FALSE GROUP BY p.id HAVING COUNT(*) > 1 LIMIT 1", (rs, i) -> rs.getBytes(1));
        UUID pincode = uuid(pincodes.get(0));
        List<PincodeAreaService.Row> rows = pincodeAreas.list(pincode);
        PincodeAreaService.Row row = rows.get(0);
        String oldName = row.areaName();

        assertThat(pincodeAreas.update(pincode, row.link().getId(), null, null, null, " Shivaji Nagar East ").areaName())
                .isEqualTo("Shivaji Nagar East");
        assertThat(pincodeAreas.list(pincode)).extracting(PincodeAreaService.Row::areaName).contains("Shivaji Nagar East").doesNotContain(oldName);
        // A second rename keeps the first name for the directory.
        pincodeAreas.update(pincode, row.link().getId(), null, null, null, "Shivaji Nagar West");

        String[] place = jdbc.queryForObject("SELECT ci.name, d.name, s.name, c.name FROM master_areas a JOIN master_cities ci ON ci.id = a.city_id "
                        + "JOIN master_districts d ON d.id = ci.district_id JOIN master_states s ON s.id = d.state_id "
                        + "JOIN master_countries c ON c.id = s.country_id WHERE a.id = ?",
                (rs, i) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)}, (Object) bytes(row.link().getAreaId()));
        assertThat(resolver.resolveArea(new PostOffice(oldName, place[0], place[1], place[2], place[3])).area().getId()).isEqualTo(row.link().getAreaId());
    }

    @Test
    void aNameTheCityAlreadyHasIsRefused() {
        byte[][] pair = jdbc.queryForObject("SELECT l1.pincode_id, l1.id, l2.area_id FROM master_pincode_areas l1 "
                        + "JOIN master_pincode_areas l2 ON l2.pincode_id = l1.pincode_id AND l2.id <> l1.id AND l2.deleted = FALSE "
                        + "JOIN master_areas a1 ON a1.id = l1.area_id JOIN master_areas a2 ON a2.id = l2.area_id AND a2.city_id = a1.city_id "
                        + "WHERE l1.deleted = FALSE LIMIT 1",
                (rs, i) -> new byte[][]{rs.getBytes(1), rs.getBytes(2), rs.getBytes(3)});
        String taken = jdbc.queryForObject("SELECT name FROM master_areas WHERE id = ?", String.class, (Object) pair[2]);

        assertThatThrownBy(() -> pincodeAreas.update(uuid(pair[0]), uuid(pair[1]), null, null, null, taken))
                .isInstanceOf(DuplicateResourceException.class);
    }

    private static UUID uuid(byte[] b) {
        ByteBuffer buffer = ByteBuffer.wrap(b);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
