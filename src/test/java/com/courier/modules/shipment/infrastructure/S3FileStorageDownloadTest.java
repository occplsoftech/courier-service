package com.courier.modules.shipment.infrastructure;

import com.courier.modules.shipment.infrastructure.S3Properties;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Signed links are made offline from static keys, so no bucket is needed. */
class S3FileStorageDownloadTest {

    private final S3Properties props = props();
    private final S3FileStorage storage = new S3FileStorage(mock(S3Client.class), S3Presigner.builder().region(Region.AP_SOUTH_1)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("AKIDEXAMPLE", "secret"))).build(), props);
    private final String stored = "https://pod-bucket.s3.ap-south-1.amazonaws.com/c/s/att_pod-1.jpg";

    private static S3Properties props() {
        S3Properties p = new S3Properties();
        p.setBucket("pod-bucket");
        p.setRegion("ap-south-1");
        return p;
    }

    @Test
    void downloadLinkAsksForAnAttachmentWithTheGivenName() {
        String url = URLDecoder.decode(storage.presignDownload(stored, Duration.ofMinutes(15), "POD-2611 (1).jpg"), StandardCharsets.UTF_8);
        assertThat(url).contains("response-content-disposition=attachment; filename=\"POD-2611__1_.jpg\"");
        assertThat(url).contains("/c/s/att_pod-1.jpg");
    }

    @Test
    void viewLinkHasNoDisposition() {
        assertThat(storage.presignGet(stored, Duration.ofMinutes(15))).doesNotContain("response-content-disposition");
    }

    @Test
    void anOutsideAddressComesBackUnchanged() {
        assertThat(storage.presignDownload("https://example.com/x.jpg", Duration.ofMinutes(1), "a.jpg")).isEqualTo("https://example.com/x.jpg");
    }
}
