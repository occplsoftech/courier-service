package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.storage.SignedLinks;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.UserLookupPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A proof photo (kind PROOF) is never the POD photo: {@code podPhotoUrl} reads only the newest {@code PHOTO}. */
class ShipmentPodPhotoUrlIgnoresProofTest {

    private final SignedLinks links = mock(SignedLinks.class);
    private final ShipmentMapper mapper = new ShipmentMapper(mock(UserLookupPort.class), links);

    private static ShipmentAsset asset(String kind, String url) {
        return ShipmentAsset.builder().assetType(ShipmentAssetType.POD).kind(kind).assetUrl(url).build();
    }

    @Test
    @DisplayName("podPhotoUrlIgnoresProof")
    void podPhotoUrlIgnoresProof() {
        when(links.of("https://b/pod.jpg")).thenReturn("signed-pod");
        when(links.of("https://b/proof.jpg")).thenReturn("signed-proof");
        // newest first: the proof is newer than the POD photo
        List<ShipmentAsset> assets = List.of(asset("PROOF", "https://b/proof.jpg"), asset("PHOTO", "https://b/pod.jpg"));

        assertThat(mapper.toResponse(new Shipment(), List.of(), null, assets, null).podPhotoUrl()).isEqualTo("signed-pod");
        assertThat(mapper.toResponse(new Shipment(), List.of(), null, List.of(asset("PROOF", "https://b/proof.jpg")), null)
                .podPhotoUrl()).isNull();
    }
}
